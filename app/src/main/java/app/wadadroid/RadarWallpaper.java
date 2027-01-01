// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.animation.ValueAnimator;
import android.app.WallpaperColors;
import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.SweepGradient;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import java.util.ArrayList;
import java.util.List;

/**
 * The radar as a live wallpaper. It shows what the radar widget shows, but no names: a wallpaper is
 * also on the lock screen. The sweep turns only while someone can see it, for a minute at most, and
 * not at all while Android saves power or animations are off.
 */
public class RadarWallpaper extends WallpaperService {
    private static final int TURN_MS = 8000, FRAME_MS = 50, SWEEP_MS = 60000;
    private static final List<Look> looks = new ArrayList<>();   // main thread only
    private static final Handler main = new Handler(Looper.getMainLooper());

    @Override public Engine onCreateEngine() { return new Look(); }

    /** Is it this phone's wallpaper, on the home screen or the lock screen? */
    static boolean isSet(Context c) {
        try {
            WallpaperManager m = WallpaperManager.getInstance(c);
            return ours(c, m.getWallpaperInfo()) || Build.VERSION.SDK_INT >= 34 && ours(c, m.getWallpaperInfo(WallpaperManager.FLAG_LOCK));
        } catch (RuntimeException e) { return false; }
    }

    private static boolean ours(Context c, WallpaperInfo i) { return i != null && i.getPackageName().equals(c.getPackageName()); }

    /** Android's own preview, where the user decides. False if this phone has none. */
    static boolean offer(Context c) {
        Intent own = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, new ComponentName(c, RadarWallpaper.class));
        for (Intent i : new Intent[]{own, new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)})
            try { c.startActivity(i); return true; } catch (ActivityNotFoundException | SecurityException ignored) { }
        return false;
    }

    /** New nodes were saved. Any thread. */
    static void changed() { main.post(() -> { for (Look l : looks) l.stale(); }); }

    final class Look extends Engine {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable frame = this::frame;
        private Radar radar = new Radar();
        private boolean stale = true, visible, ready;
        private long since;              // it became visible
        private int w, h;
        private SweepGradient beam;

        @Override
        public void onCreate(SurfaceHolder s) {
            super.onCreate(s);
            looks.add(this);
            if (!isPreview()) Radio.get(RadarWallpaper.this).hold();
        }

        @Override
        public void onDestroy() {
            looks.remove(this);
            main.removeCallbacks(frame);
            if (!isPreview()) Radio.get(RadarWallpaper.this).hold();
            super.onDestroy();
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder s, int format, int width, int height) {
            super.onSurfaceChanged(s, format, width, height);
            w = width;
            h = height;
            beam = new SweepGradient(0, 0, new int[]{0, 0, 0x8019D6C2}, new float[]{0, 0.8f, 1});
            ready = true;
            frame();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder s) {
            ready = false;
            main.removeCallbacks(frame);
            super.onSurfaceDestroyed(s);
        }

        /** Android asks for a picture before it shows one. */
        @Override public void onSurfaceRedrawNeeded(SurfaceHolder s) { frame(); }

        @Override
        public void onVisibilityChanged(boolean now) {
            visible = now;
            main.removeCallbacks(frame);
            if (!now) return;
            since = SystemClock.uptimeMillis();
            if (stale) load();
            frame();
        }

        @Override
        public WallpaperColors onComputeColors() {
            return Build.VERSION.SDK_INT < 27 ? null
                    : new WallpaperColors(Color.valueOf(0xFF000400), Color.valueOf(0xFF19D6C2), Color.valueOf(0xFFFFC857));
        }

        void stale() { stale = true; if (visible) load(); }

        private void load() {
            stale = false;
            Context c = RadarWallpaper.this;
            MeshStore.get(c).work(() -> {
                MeshData d = MeshStore.read(c);
                double[] from = Here.of(c, d).at;
                Radar r = Radar.of(d, System.currentTimeMillis(), from != null ? from : MapWidget.middle(d));
                main.post(() -> { radar = r; if (visible && !sweeps()) frame(); });
            });
        }

        private boolean sweeps() {
            return visible && SystemClock.uptimeMillis() - since < SWEEP_MS && ValueAnimator.areAnimatorsEnabled()
                    && !getSystemService(PowerManager.class).isPowerSaveMode();
        }

        private void frame() {
            main.removeCallbacks(frame);
            if (!ready) return;
            boolean sweep = sweeps();
            SurfaceHolder s = getSurfaceHolder();
            Canvas g = null;
            try {
                g = s.lockHardwareCanvas();
                if (g != null) draw(g, sweep ? (SystemClock.uptimeMillis() - since) % TURN_MS * 360f / TURN_MS : -1);
            } catch (IllegalStateException | IllegalArgumentException ignored) {   // the surface is going away
            } finally {
                if (g != null) try { s.unlockCanvasAndPost(g); } catch (IllegalStateException | IllegalArgumentException ignored) { }
            }
            if (sweep) main.postDelayed(frame, FRAME_MS);
        }

        /** at: where the beam is, in degrees from north; negative without one. */
        private void draw(Canvas g, float at) {
            float dp = getResources().getDisplayMetrics().density, reach = Math.min(w, h) / 2f - 20 * dp;
            g.drawColor(0xFF000400);
            g.translate(w / 2f, h > w ? h * 0.45f : h / 2f);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1, dp));
            p.setColor(0x4019D6C2);
            for (int k = 1; k <= 3; k++) g.drawCircle(0, 0, reach * k / 3, p);
            g.drawLine(-reach, 0, reach, 0, p);
            g.drawLine(0, -reach, 0, reach, p);
            p.setColor(0xFF19D6C2);   // north
            p.setStrokeWidth(3 * dp);
            g.drawLine(0, -reach - 5 * dp, 0, -reach + 5 * dp, p);
            p.setStyle(Paint.Style.FILL);
            if (at >= 0) {
                g.save();
                g.rotate(at - 90);   // a gradient begins in the east
                p.setColor(Color.WHITE);
                p.setShader(beam);
                g.drawCircle(0, 0, reach, p);
                p.setShader(null);
                g.restore();
            }
            p.setColor(0xFF19D6C2);
            g.drawCircle(0, 0, 4 * dp, p);
            for (int i = radar.dots.size() - 1; i >= 0; i--) {
                Radar.Dot n = radar.dots.get(i);
                double a = Math.toRadians(n.bearing), q = Radar.radius(n.km, radar.reach()) * reach;
                float x = (float) (Math.sin(a) * q), y = (float) (-Math.cos(a) * q);
                float age = at < 0 ? 0.4f : (float) ((at - n.bearing + 720) % 360) / 360;   // since the beam passed: 0 to 1
                int color = n.fresh ? 0xFFC857 : 0x9DB5B1;
                if (at >= 0 && age < 0.15f) {   // an echo
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(1.5f * dp);
                    p.setColor((int) (160 * (1 - age / 0.15f)) << 24 | color);
                    g.drawCircle(x, y, (5 + 80 * age) * dp, p);
                }
                p.setStyle(n.fresh ? Paint.Style.FILL : Paint.Style.STROKE);
                p.setStrokeWidth(2 * dp);
                p.setColor((int) (110 + 145 * (1 - age) * (1 - age)) << 24 | color);
                g.drawCircle(x, y, (n.fresh ? 5 : 4) * dp, p);
            }
        }
    }
}
