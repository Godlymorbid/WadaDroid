// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.WallpaperColors;
import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.Choreographer;
import android.view.Surface;
import android.view.SurfaceHolder;

import app.wadadroid.RadarLook.Choice;

import java.util.ArrayList;
import java.util.List;

/**
 * The radar as a live wallpaper, looking as the user chose in {@link RadarSetup}. It shows what the
 * radar widget shows, and names only if the user wants them: a wallpaper is also on the lock screen.
 * It moves only while someone can see it, not longer than was chosen, and not at all while Android
 * saves power or animations are off.
 */
public class RadarWallpaper extends WallpaperService {
    private static final List<Look> looks = new ArrayList<>();   // main thread only
    private static volatile boolean there, seen;                 // one is running; someone can see it
    /** With "From phone": the phone's color when that was chosen. */
    static final String SEED = "seed";
    private static final Handler main = new Handler(Looper.getMainLooper());

    @Override public Engine onCreateEngine() { return new Look(); }

    /** Text or display size, or the phone's colors. */
    @Override
    public void onConfigurationChanged(Configuration now) {
        super.onConfigurationChanged(now);
        restyle(false);
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("wallpaper", Context.MODE_PRIVATE); }
    static RadarLook look(Context c) { return RadarLook.of(prefs(c).getAll()); }

    /** Is it this phone's wallpaper, on the home screen or the lock screen? */
    static boolean isSet(Context c) {
        try {
            WallpaperManager m = WallpaperManager.getInstance(c);
            return ours(c, m.getWallpaperInfo()) || Build.VERSION.SDK_INT >= 34 && ours(c, m.getWallpaperInfo(WallpaperManager.FLAG_LOCK));
        } catch (RuntimeException e) { return false; }
    }

    /** On the home screen and the lock screen: nothing left to set. */
    static boolean isSetEverywhere(Context c) {
        try {
            WallpaperManager m = WallpaperManager.getInstance(c);
            return ours(c, m.getWallpaperInfo()) && (m.getWallpaperId(WallpaperManager.FLAG_LOCK) < 0
                    || Build.VERSION.SDK_INT >= 34 && ours(c, m.getWallpaperInfo(WallpaperManager.FLAG_LOCK)));   // below 0: it has none of its own
        } catch (RuntimeException e) { return false; }
    }

    private static boolean ours(Context c, WallpaperInfo i) { return i != null && i.getPackageName().equals(c.getPackageName()); }

    /** Is there one to draw for? As good as {@link #isSet}, without asking Android. */
    static boolean isRunning() { return there; }

    /** Android's own preview, where the user decides. False if this phone has none. */
    static boolean offer(Context c) {
        Intent own = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, new ComponentName(c, RadarWallpaper.class));
        for (Intent i : new Intent[]{own, new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)})
            try { c.startActivity(i); return true; } catch (ActivityNotFoundException | SecurityException ignored) { }
        return false;
    }

    /** New nodes were saved. On the store's thread, which owns d; null: what was saved has to be read. */
    static void changed(Context c, MeshData d) {
        if (!there) return;
        Radar r = seen && d != null ? around(c, d) : null;   // nobody looks: worked out when somebody does
        main.post(() -> { for (Look l : looks) l.got(r); });
    }

    /** The user chose something else. done: for now, so Android may take its own colors from it. Main thread. */
    static void restyle(boolean done) { for (Look l : looks) l.style(done); }

    /** Seen from the radio or this phone, or else from the middle of the nodes. */
    static Radar around(Context c, MeshData d) {
        double[] from = Here.of(c, d).at;
        return Radar.of(d, System.currentTimeMillis(), from != null ? from : MapWidget.middle(d));
    }

    static boolean mayMove(Context c) {
        return ValueAnimator.areAnimatorsEnabled() && !c.getSystemService(PowerManager.class).isPowerSaveMode();
    }

    private static void count() {
        boolean any = false;
        for (Look l : looks) any |= l.visible;
        there = !looks.isEmpty();
        seen = any;
    }

    final class Look extends Engine {
        private static final int CHECK_MS = 1000;

        private final Context c = RadarWallpaper.this;
        private final RadarScene scene = new RadarScene(c);
        private final Runnable frame = this::frame, watch = this::watch;
        private final Choreographer.FrameCallback vsync = t -> onVsync();
        private final BroadcastReceiver lock = new BroadcastReceiver() {   // the screen went off, or was unlocked
            @Override public void onReceive(Context x, Intent i) { checked = 0; frame(); }
        };
        private RadarLook look = look(c);
        private boolean stale = true, visible, ready, listens;
        private boolean may, mayName;    // move; show names
        private boolean named;           // the last picture had names
        private long since;              // it became visible
        private long checked, drawn;
        private float rate;

        @Override
        public void onCreate(SurfaceHolder s) {
            super.onCreate(s);
            looks.add(this);
            count();
            style(false);
            if (!isPreview()) Radio.get(c).hold();
        }

        @Override
        public void onDestroy() {
            looks.remove(this);
            count();
            stop();
            listen(false);
            if (!isPreview()) Radio.get(c).hold();
            super.onDestroy();
        }

        void style(boolean done) {
            look = look(c);
            scene.look(look);
            listen(hides());
            again();
            if (visible || named) frame();   // out of sight too: the last picture shows again before the next one
            if (done && Build.VERSION.SDK_INT >= 27) notifyColorsChanged();
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder s, int format, int width, int height) {
            super.onSurfaceChanged(s, format, width, height);
            scene.size(width, height);
            ready = true;
            rate = 0;
            frame();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder s) {
            ready = false;
            stop();
            super.onSurfaceDestroyed(s);
        }

        /** Android asks for a picture before it shows one. */
        @Override public void onSurfaceRedrawNeeded(SurfaceHolder s) { frame(); }

        @Override
        public void onVisibilityChanged(boolean now) {
            visible = now;
            count();
            stop();
            again();
            if (!now) {
                if (named && hides() && locked()) frame();   // whoever switches the screen on next may not know the code
                return;
            }
            if (look.get(Choice.COLOR) == RadarLook.PHONE) scene.look(look);   // Android's colors may be others by now
            if (stale) load();
            frame();
        }

        /** A tap on an empty spot of the home screen, after it came to rest: once more. */
        @Override
        public Bundle onCommand(String what, int x, int y, int z, Bundle more, boolean answer) {
            if (WallpaperManager.COMMAND_TAP.equals(what) && visible && look.moves() && !moves(SystemClock.uptimeMillis())) {
                again();
                frame();
            }
            return null;
        }

        private void again() {
            since = SystemClock.uptimeMillis();
            checked = 0;
        }

        @Override
        public WallpaperColors onComputeColors() {
            if (Build.VERSION.SDK_INT < 27) return null;
            int[] k = RadarScene.colors(c, look);
            // Android makes the phone's own colors from the first one that is not gray. With "From phone" that must
            // stay what it was when that was chosen, or the phone's colors would move on with every change.
            int first = look.get(Choice.COLOR) == RadarLook.PHONE ? prefs(c).getInt(SEED, k[0]) : k[0];
            if (Build.VERSION.SDK_INT >= 31)
                return new WallpaperColors(Color.valueOf(0xFF000000 | first), Color.valueOf(0xFF000000 | k[1]), Color.valueOf(0xFF000000 | k[3]), WallpaperColors.HINT_SUPPORTS_DARK_THEME);
            return new WallpaperColors(Color.valueOf(0xFF000000 | k[3]), Color.valueOf(0xFF000000 | k[0]), Color.valueOf(0xFF000000 | k[1]));
        }

        // ---- the nodes ----

        void got(Radar r) {
            if (r == null) { stale = true; if (visible) load(); return; }
            stale = false;
            scene.radar(r);
            if (visible && !moves(SystemClock.uptimeMillis())) frame();
        }

        private void load() {
            stale = false;
            MeshStore.get(c).work(() -> {
                Radar r = around(c, MeshStore.get(c).latest());
                main.post(() -> { if (!stale) got(r); });
            });
        }

        // ---- names, and who may read them ----

        private boolean hides() { return look.is(Choice.NAMES) && look.is(Choice.LOCKED) && !isPreview(); }

        private boolean locked() {
            return !getSystemService(PowerManager.class).isInteractive() || getSystemService(KeyguardManager.class).isKeyguardLocked()
                    || Build.VERSION.SDK_INT >= 34 && getWallpaperFlags() == WallpaperManager.FLAG_LOCK;
        }

        private void listen(boolean on) {
            if (on == listens) return;
            listens = on;
            if (!on) { unregisterReceiver(lock); return; }
            IntentFilter f = new IntentFilter(Intent.ACTION_USER_PRESENT);   // only Android can send these
            f.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(lock, f);
        }

        // ---- frames ----

        private boolean moves(long now) { return visible && may && look.strength(now - since) > 0; }

        private void stop() {
            main.removeCallbacks(frame);
            main.removeCallbacks(watch);
            Choreographer.getInstance().removeFrameCallback(vsync);
        }

        private void onVsync() {
            if (SystemClock.uptimeMillis() - drawn < 12) Choreographer.getInstance().postFrameCallback(vsync);   // a 120 Hz screen: every second time
            else frame();
        }

        private void frame() {
            stop();
            if (!ready) return;
            long now = SystemClock.uptimeMillis();
            if (checked == 0 || now - checked >= CHECK_MS) {
                checked = now;
                may = mayMove(c);
                mayName = look.is(Choice.NAMES) && !(hides() && locked());
            }
            boolean moves = moves(now);
            pace(!moves ? 0 : look.is(Choice.SMOOTH) ? 60 : 20);
            drawn = now;
            SurfaceHolder s = getSurfaceHolder();
            Canvas g = null;
            try {
                g = s.lockHardwareCanvas();
                if (g != null) {
                    scene.draw(g, look.turn(now - since), moves ? look.strength(now - since) : 0, mayName);
                    if (named != mayName) Log.i(WidgetKit.TAG, "wallpaper: names " + (mayName ? "shown" : "hidden"));
                    named = mayName;
                }
            } catch (IllegalStateException | IllegalArgumentException ignored) {   // the surface is going away
            } finally {
                if (g != null) try { s.unlockCanvasAndPost(g); } catch (IllegalStateException | IllegalArgumentException ignored) { }
            }
            if (!moves) {
                if (visible && mayName && hides()) main.postDelayed(watch, CHECK_MS);
                return;
            }
            if (look.is(Choice.SMOOTH)) Choreographer.getInstance().postFrameCallback(vsync);
            else main.postAtTime(frame, Math.max(now + 50, SystemClock.uptimeMillis() + 5));
        }

        /** At rest with names: the phone can be locked while its screen stays on, and then nothing else tells it. */
        private void watch() {
            if (!locked()) { main.postDelayed(watch, CHECK_MS); return; }
            checked = 0;
            frame();
        }

        /** Tells Android how many frames come, so that a fast screen need not stay fast for them. 0: none. */
        private void pace(float fps) {
            if (Build.VERSION.SDK_INT < 30 || fps == rate) return;
            rate = fps;
            try { getSurfaceHolder().getSurface().setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT); }
            catch (IllegalStateException | IllegalArgumentException ignored) { }
        }
    }
}
