// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.Build;
import android.text.TextPaint;
import android.text.TextUtils;

import app.wadadroid.RadarLook.Choice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws the radar wallpaper, for the wallpaper itself and for the preview in its settings. What does
 * not move is worked out once, when something changed: a frame only draws. Main thread only.
 */
final class RadarScene {
    private static final float ECHO = 0.15f, STILL = 0.4f;   // in turns since the beam passed
    private static final float EDGE = 0.95f;                  // where the beam is brightest: not at 1, where the gradient starts over and shows a seam
    private static final int FEW = 5, MANY = 40;             // names
    private static final int RING_MS = 1800, LINE_MS = 3000, STEP_MS = 300, PACKETS = 8;

    /** A packet the radio heard, and the way it took. */
    private static final class Packet {
        String[] trail;   // keys; "": not known
        long at;
        int step;         // ms from one to the next
        long ms;          // until nothing of it is left to draw
    }

    private static final class Spot {
        String key;
        float x, y, bearing, radius;   // radius: 0 to 1
        boolean fresh;
        String name;                   // null: none, or no room for it
        float nameX, nameY;
    }

    /** Where packets went, for as long as the user wants to see it. */
    private static final class Line {
        float x, y, toX, toY;
        long at;       // by the phone's clock
        float flash;   // a packet came by just now
    }

    private final Context c;
    private float dp;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private float nameSize, farSize;
    private RadarLook look = RadarLook.of(java.util.Collections.emptyMap());
    private Radar radar = new Radar();
    private final List<Packet> heard = new ArrayList<>();
    private int w, h;
    private boolean old = true;        // something changed since it was worked out

    private int main, dot, aged, back;
    private float light, x, y, reach;
    private Shader beam, wave, glow;
    private final List<Spot> spots = new ArrayList<>();
    private final Map<String, Line> lines = new HashMap<>();
    private boolean fades;             // the last picture had some
    private final String[] far = new String[3];

    RadarScene(Context c) { this.c = c; }

    void look(RadarLook l) { look = l; old = true; if (!l.live()) quiet(); }
    void radar(Radar r) { radar = r; old = true; }
    void size(int w, int h) { if (this.w != w || this.h != h) { this.w = w; this.h = h; old = true; } }

    /** Shows the way a packet took, from one node to the next and to the middle. */
    void heard(String[] trail, long now) {
        if (heard.size() == PACKETS) heard.remove(0);
        Packet k = new Packet();
        k.trail = trail;
        k.at = now;
        k.step = Math.min(STEP_MS, 2400 / trail.length);
        k.ms = (long) trail.length * k.step + LINE_MS;
        if (!old) k.ms = lasts(k);   // else work() does it
        heard.add(k);
    }

    /** Forget the packets: it has to stand still, or shows something else now. */
    void quiet() { heard.clear(); }

    /** As {@link #packet} draws it: lines fade longer than rings. */
    private long lasts(Packet k) {
        int n = k.trail.length, last = -1;
        boolean from = false;
        for (int i = 0; i <= n; i++) {
            boolean to = i < n && spot(k.trail[i]) != null;
            if (from && (to || i == n && radar.here)) return (long) n * k.step + LINE_MS;
            if (to || i == n && !from && last >= 0) last = i;
            from = to;
        }
        return (long) Math.max(0, last) * k.step + RING_MS;
    }

    /** Is there still something of it to draw? */
    boolean rings(long now) {
        heard.removeIf(k -> now - k.at >= k.ms);
        return !heard.isEmpty();
    }

    /** When the next picture is due if nothing moves, in ms. 0: never. */
    long next() { return fades ? RadarLook.stepMs(look.fadeMs()) : 0; }

    /** Any of the nodes in the picture, for the preview. */
    String some(int n) { return spots.isEmpty() ? "" : spots.get(n % spots.size()).key; }

    /** {radar, heard lately, older, background}, without an alpha. */
    static int[] colors(Context c, RadarLook l) {
        int k = l.get(Choice.COLOR);
        if (k == RadarLook.PHONE && Build.VERSION.SDK_INT >= 31)
            return new int[]{c.getColor(android.R.color.system_accent1_300), c.getColor(android.R.color.system_accent3_200),
                    c.getColor(android.R.color.system_neutral2_400), hsv(hue(c.getColor(android.R.color.system_accent1_300)), 1, 0.02f)};
        if (k == RadarLook.OWN) {
            float h = l.get(Choice.HUE);
            return new int[]{hsv(h, 0.75f, 0.95f), hsv((h + 200) % 360, 0.35f, 1), hsv(h, 0.2f, 0.7f), hsv(h, 1, 0.02f)};
        }
        return RadarLook.COLORS[k < RadarLook.COLORS.length ? k : 0];
    }

    /** Android's own color, which it made from a wallpaper. */
    static int phone(Context c) { return Build.VERSION.SDK_INT >= 31 ? c.getColor(android.R.color.system_accent1_300) : 0xFF000000 | RadarLook.COLORS[0][0]; }

    private static int hsv(float h, float s, float v) { return Color.HSVToColor(new float[]{h, s, v}); }
    private static float hue(int color) { float[] f = new float[3]; Color.colorToHSV(color, f); return f[0]; }

    private static int with(int color, float alpha) { return Math.round(255 * Math.max(0, Math.min(1, alpha))) << 24 | color & 0xFFFFFF; }

    /** With the brightness that was chosen. */
    private int lit(int color, float alpha) { return with(color, alpha * light); }

    // ---- once ----

    private void work() {
        old = false;
        dp = c.getResources().getDisplayMetrics().density;
        float more = Math.min(1.5f, WidgetKit.textScale(c));
        nameSize = 12 * dp * more;
        farSize = 10 * dp * more;
        int[] k = colors(c, look);
        main = k[0]; dot = k[1]; aged = k[2]; back = k[3];
        light = look.get(Choice.LIGHT) / 100f;
        float edge = 20 * dp, most = Math.max(1, Math.min(w, h) / 2f - edge);
        reach = most * look.size();
        x = w / 2f;
        y = h > w ? Math.max(reach + edge, Math.min(h - reach - edge, h * look.place())) : h / 2f;
        beam = new SweepGradient(0, 0, new int[]{0, 0, with(main, 0.5f), 0, 0}, new float[]{0, EDGE - 0.2f, EDGE, EDGE + 50f / look.turnMs(), 1});   // a soft edge, one step wide
        wave = new RadialGradient(0, 0, 1, new int[]{0, 0, with(main, 0.4f)}, new float[]{0, 0.6f, 1}, Shader.TileMode.CLAMP);
        int b = look.get(Choice.BACK);
        glow = b != RadarLook.GLOW ? null : new RadialGradient(x, y, Math.max(w, h) * 0.6f, lit(main, 0.22f), 0, Shader.TileMode.CLAMP);
        if (b == RadarLook.TINT) back = hsv(hue(main), sat(main) < 0.1f ? 0 : 0.6f, 0.13f);
        spots.clear();
        for (Radar.Dot n : radar.dots) {
            if (!n.fresh && !look.is(Choice.OLD)) continue;
            Spot s = new Spot();
            s.key = n.key;
            s.radius = (float) Radar.radius(n.km, radar.reach());
            s.bearing = (float) n.bearing;
            double a = Math.toRadians(n.bearing);
            s.x = (float) Math.sin(a) * s.radius * reach;
            s.y = (float) -Math.cos(a) * s.radius * reach;
            s.fresh = n.fresh;
            s.name = n.name;
            spots.add(s);
        }
        for (Packet one : heard) one.ms = lasts(one);
        lines.clear();
        if (look.fadeMs() > 0) for (Map.Entry<String, Long> e : radar.lines.entrySet()) place(e.getKey(), e.getValue());
        write();
    }

    /** null: one of its ends is not in the picture. */
    private Line place(String key, long at) {
        Line l = new Line();
        String[] ends = key.split(">");
        for (int i = 0; i < 2; i++) {
            float ex = 0, ey = 0;
            if (!ends[i].equals(MeshData.ME)) {
                Spot s = null;
                for (Spot one : spots) if (one.key.startsWith(ends[i])) { s = one; break; }
                if (s == null) return null;
                ex = s.x;
                ey = s.y;
            } else if (!radar.here) return null;
            if (i == 0) { l.x = ex; l.y = ey; } else { l.toX = ex; l.toY = ey; }
        }
        l.at = at;
        lines.put(key, l);
        return l;
    }

    private static float sat(int color) { float[] f = new float[3]; Color.colorToHSV(color, f); return f[1]; }

    /** Finds room for the words: nearest first, and none over another. */
    private void write() {
        List<RectF> taken = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            far[k] = null;
            if (!look.is(Choice.FAR) || radar.reach() <= 0 || !radar.here) continue;
            far[k] = RadarWidget.distance(radar.reach() * (k + 1) * (k + 1) / 9, RadarWidget.miles());   // the radius is the root of the distance
            text.setTextSize(farSize);
            float top = -reach * (k + 1) / 3;
            taken.add(new RectF(0, top, 5 * dp + text.measureText(far[k]), top + farSize * 1.4f));
        }
        for (Spot s : spots) taken.add(new RectF(s.x - 6 * dp, s.y - 6 * dp, s.x + 6 * dp, s.y + 6 * dp));
        int mode = look.get(Choice.NAMES), left = mode == 0 ? 0 : mode == RadarLook.NEAREST ? FEW : MANY;
        text.setTextSize(nameSize);
        RectF box = new RectF();
        for (Spot s : spots) {
            String name = s.name;
            s.name = null;
            if (left == 0 || TextUtils.isEmpty(name)) continue;
            name = TextUtils.ellipsize(name, text, 130 * dp, TextUtils.TruncateAt.END).toString();
            float wide = text.measureText(name), gap = 9 * dp;
            float[][] places = {{s.x + gap, s.y + nameSize * 0.35f}, {s.x - gap - wide, s.y + nameSize * 0.35f},
                    {s.x - wide / 2, s.y + gap + nameSize * 0.8f}, {s.x - wide / 2, s.y - gap - nameSize * 0.1f}};
            for (float[] at : places) {
                box.set(at[0] - dp, at[1] - nameSize, at[0] + wide + dp, at[1] + nameSize * 0.25f);
                if (box.left + x < 4 * dp || box.right + x > w - 4 * dp || !free(box, taken)) continue;
                s.name = name;
                s.nameX = at[0];
                s.nameY = at[1];
                taken.add(new RectF(box));
                left--;
                break;
            }
        }
    }

    private static boolean free(RectF box, List<RectF> taken) {
        for (RectF t : taken) if (RectF.intersects(t, box)) return false;
        return true;
    }

    // ---- every frame ----

    /** turn: how far it is, 0 to 1. strength: 0 stands still, 1 moves fully. now: for the rings of {@link #heard}. */
    void draw(Canvas g, float turn, float strength, boolean names, long now) {
        if (w == 0 || h == 0) return;
        if (old) work();
        int move = look.get(Choice.MOVE);
        g.drawColor(0xFF000000 | back);
        if (glow != null) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            p.setShader(glow);
            g.drawPaint(p);
            p.setShader(null);
        }
        g.save();
        g.translate(x, y);
        if (look.is(Choice.RINGS)) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1, dp));
            p.setColor(lit(main, 0.25f));
            for (int k = 1; k <= 3; k++) g.drawCircle(0, 0, reach * k / 3, p);
            g.drawLine(-reach, 0, reach, 0, p);
            g.drawLine(0, -reach, 0, reach, p);
        }
        p.setColor(lit(main, 1));   // north
        p.setStrokeWidth(3 * dp);
        g.drawLine(0, -reach - 5 * dp, 0, -reach + 5 * dp, p);
        p.setStyle(Paint.Style.FILL);
        if (strength > 0 && move != RadarLook.PING) mover(g, move, turn, strength);
        if (far[0] != null) {
            text.setTextSize(farSize);
            text.setColor(lit(main, 0.75f));
            for (int k = 0; k < 3; k++) g.drawText(far[k], 4 * dp, -reach * (k + 1) / 3 + farSize * 1.15f, text);
        }
        fades = false;
        if (look.fadeMs() > 0) lines(g, now);
        for (int i = spots.size() - 1; i >= 0; i--) {
            Spot s = spots.get(i);
            float age = strength == 0 ? STILL : RadarLook.since(move, turn, s.bearing, s.radius);
            int color = s.fresh ? dot : aged;
            if (strength > 0 && age < ECHO) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.5f * dp);
                p.setColor(lit(color, 0.63f * strength * (1 - age / ECHO)));
                g.drawCircle(s.x, s.y, (5 + (move == RadarLook.PING ? 130 : 80) * age) * dp, p);
            }
            p.setStyle(s.fresh ? Paint.Style.FILL : Paint.Style.STROKE);   // the shape tells it too, not only the color
            p.setStrokeWidth(2 * dp);
            p.setColor(lit(color, 0.43f + 0.57f * (bright(STILL) * (1 - strength) + bright(age) * strength)));
            g.drawCircle(s.x, s.y, (s.fresh ? 5 : 4) * dp, p);
        }
        if (radar.here) {   // the radio itself: open while it is not connected, and nothing if nobody knows where it is
            p.setStyle(radar.linked ? Paint.Style.FILL : Paint.Style.STROKE);
            p.setStrokeWidth(2 * dp);
            p.setColor(lit(main, 1));
            g.drawCircle(0, 0, 4 * dp, p);
        }
        for (Packet k : heard) packet(g, k, now - k.at);
        if (names && look.is(Choice.NAMES)) {
            text.setTextSize(nameSize);
            for (Spot s : spots) {
                if (s.name == null) continue;
                text.setColor(lit(s.fresh ? dot : aged, 0.85f));
                g.drawText(s.name, s.nameX, s.nameY, text);
            }
        }
        g.restore();
    }

    private void lines(Canvas g, long now) {
        long clock = System.currentTimeMillis();
        for (Line l : lines.values()) l.flash = 0;
        for (Packet k : heard) came(k, now - k.at, clock);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * dp);
        for (Line l : lines.values()) {
            float left = RadarLook.left(clock - l.at, look.fadeMs());
            fades |= left > 0;
            float a = Math.max(l.flash, 0.6f * left);
            if (a <= 0) continue;
            p.setColor(lit(main, a));
            g.drawLine(l.x, l.y, l.toX, l.toY, p);
        }
    }

    /** What this packet has behind it stays. As in {@link #packet}, which draws what is still on its way. */
    private void came(Packet k, long ms, long clock) {
        int n = k.trail.length;
        for (int i = 1; i <= n && ms >= i * k.step; i++) {
            Spot from = spot(k.trail[i - 1]), to = i < n ? spot(k.trail[i]) : null;
            if (from == null || i < n && to == null || from == to) continue;
            long since = ms - i * k.step;
            String key = MeshData.line(from.key, to == null ? MeshData.ME : to.key);
            Line l = lines.get(key);
            if (l == null) l = place(key, 0);
            if (l == null) continue;
            l.at = Math.max(l.at, clock - since);
            l.flash = Math.max(l.flash, 0.9f * (1 - Math.min(1, since / (float) Math.max(1, k.ms - i * k.step))));
            radar.lines.put(key, l.at);
        }
    }

    private static float bright(float age) { return (1 - age) * (1 - age); }

    private Spot spot(String key) {
        if (!key.isEmpty()) for (Spot s : spots) if (key.equals(s.key)) return s;
        return null;
    }

    /**
     * Each node lights up when the packet gets there, and a line goes on to the next. Where one
     * of them is not known, or has no position, there is a gap. If none is, the middle lights up: something was heard.
     */
    private void packet(Canvas g, Packet k, long ms) {
        int n = k.trail.length;
        boolean any = false;
        Spot from = null;
        for (int i = 0; i <= n; i++) {
            boolean end = i == n;
            Spot to = end ? null : spot(k.trail[i]);
            any |= to != null;
            if (from != null && (to != null || end && radar.here)) line(g, from, end ? 0 : to.x, end ? 0 : to.y, ms - (i - 1) * k.step, k.step, k.ms - i * k.step);
            if (to != null) ring(g, to, (ms - i * k.step) / (float) RING_MS);
            if (end && from == null) ring(g, null, (ms - (any ? i * k.step : 0)) / (float) RING_MS);
            from = to;
        }
    }

    /** ms: since it set out. It takes step ms to get there, and then fades for the time that is left. */
    private void line(Canvas g, Spot from, float x, float y, long ms, int step, long left) {
        if (ms <= 0 || ms >= step && look.fadeMs() > 0) return;
        float way = Math.min(1, ms / (float) step), gone = Math.max(0, Math.min(1, (ms - step) / (float) left));
        float ex = from.x + (x - from.x) * way, ey = from.y + (y - from.y) * way;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * dp);
        p.setColor(lit(main, 0.9f * (1 - gone)));
        g.drawLine(from.x, from.y, ex, ey, p);
        if (way == 1) return;
        p.setStyle(Paint.Style.FILL);   // the packet itself
        g.drawCircle(ex, ey, 3.5f * dp, p);
    }

    /** Two rings, one after the other, and the node itself lights up; null: the middle. age: 0 to 1. */
    private void ring(Canvas g, Spot s, float age) {
        if (age < 0 || age >= 1) return;
        float cx = s == null ? 0 : s.x, cy = s == null ? 0 : s.y;
        int color = s == null ? main : s.fresh ? dot : aged;
        p.setStyle(Paint.Style.STROKE);
        for (float a = age * 1.35f; a > 0; a -= 0.35f) {
            if (a >= 1) continue;
            p.setStrokeWidth((2.5f - 1.5f * a) * dp);
            p.setColor(lit(color, 0.8f * bright(a)));
            g.drawCircle(cx, cy, (5 + (s == null ? 70 : 45) * (1 - bright(a))) * dp, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(lit(color, bright(age)));
        g.drawCircle(cx, cy, (s == null ? 4 : 5 + 2 * bright(age)) * dp, p);
    }

    /** The beam, or the wave that runs outward. */
    private void mover(Canvas g, int move, float turn, float strength) {
        boolean sweep = move == RadarLook.SWEEP;
        float fade = strength * light * (sweep ? 1 : 1 - turn * turn * turn);
        p.setColor(Math.round(255 * fade) << 24 | 0xFFFFFF);
        p.setShader(sweep ? beam : wave);
        g.save();
        if (sweep) {
            g.rotate((turn + 1 - EDGE) * 360 - 90);   // a gradient begins in the east
            g.drawCircle(0, 0, reach, p);
        } else {
            float r = Math.max(1, turn * reach);
            g.scale(r, r);
            g.drawCircle(0, 0, 1, p);
        }
        g.restore();
        p.setShader(null);
        p.setColor(Color.WHITE);
    }
}
