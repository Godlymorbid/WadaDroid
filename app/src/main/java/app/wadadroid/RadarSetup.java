// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import app.wadadroid.RadarLook.Choice;
import app.wadadroid.Rows.Rule;


/** How the radar wallpaper looks. Every choice shows at once, above and in the wallpaper, and is saved. */
public class RadarSetup extends Activity {
    private Rows rows;
    private Preview preview;
    private RadarLook look;
    private boolean changed, shown;
    private final Runnable again = this::nodes;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.wall_setup);
        preview = new Preview(this);
        this.<FrameLayout>findViewById(R.id.preview).addView(preview, 0);
        preview.setContentDescription(getString(R.string.wall_preview));
        rows = new Rows(this, findViewById(R.id.list));
        if (WidgetKit.textScale(this) > 1.3f) {   // large words need the whole width
            this.<LinearLayout>findViewById(R.id.still).setOrientation(LinearLayout.VERTICAL);
            findViewById(R.id.why).setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        findViewById(R.id.usual).setOnClickListener(v -> { RadarWallpaper.prefs(this).edit().clear().apply(); changed(); build(); });
        findViewById(R.id.anyway).setOnClickListener(v -> { save(Choice.ANYWAY, 1); build(); });
        build();
    }

    /** The user's own nodes, and again every few seconds: the radio may be connected by now, or the battery saver off. */
    private void nodes() {
        MeshStore.get(this).work(() -> {
            Radar r = RadarWallpaper.around(this, MeshStore.get(this).latest());
            runOnUiThread(() -> {
                if (!shown || isDestroyed()) return;
                boolean none = r.dots.isEmpty();
                preview.radar(none ? example() : r);
                TextView t = findViewById(R.id.example);
                t.setVisibility(none || !r.here ? View.VISIBLE : View.GONE);
                t.setText(!none ? R.string.wall_unplaced : r.nodes == 0 ? R.string.wall_example : R.string.wall_example_unplaced);
                preview.removeCallbacks(again);
                preview.postDelayed(again, 3000);
                still();
            });
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = true;
        if (!look.same(RadarWallpaper.look(this))) build();   // Android's own screen opens this one a second time
        boolean set = RadarWallpaper.isSetEverywhere(this);   // it may have been set just now
        Button b = findViewById(R.id.set);
        b.setText(set ? R.string.wall_done : R.string.wall_set);
        b.setOnClickListener(v -> {
            if (set) finish();
            else if (!RadarWallpaper.offer(this)) Toast.makeText(this, R.string.wall_none, Toast.LENGTH_LONG).show();
        });
        still();
        nodes();
    }

    /** Says why it cannot move now, if so, with a way to let it. */
    private void still() {
        int why = RadarWallpaper.held(this, look);
        findViewById(R.id.still).setVisibility(why == 0 ? View.GONE : View.VISIBLE);
        if (why != 0) this.<TextView>findViewById(R.id.why).setText(why);
        preview.runs(why == 0 && shown);
    }

    @Override
    protected void onPause() {
        super.onPause();
        shown = false;
        preview.runs(false);
        preview.removeCallbacks(again);
        if (changed) { changed = false; RadarWallpaper.restyle(true); }
    }

    private void changed() {
        changed = true;
        look = RadarWallpaper.look(this);
        preview.look(look);
        rows.check();
        still();
        RadarWallpaper.restyle(false);
    }

    private void save(Choice c, int value) {
        if (look.get(c) == value) return;
        SharedPreferences.Editor e = RadarWallpaper.prefs(this).edit();
        if (c == Choice.COLOR && value == RadarLook.PHONE) e.putInt(RadarWallpaper.SEED, RadarScene.phone(this));
        e.putInt(c.name(), value).apply();
        changed();
    }

    // ---- the rows ----

    private void build() {
        look = RadarWallpaper.look(this);
        preview.look(look);
        rows.clear();

        rows.head(R.string.wall_colors);
        rows.colors(R.array.wall_color_names, RadarLook.OWN + 1, look.get(Choice.COLOR), () -> look.get(Choice.COLOR), n -> save(Choice.COLOR, n));
        slider(Choice.HUE, R.string.wall_hue, () -> look.get(Choice.COLOR) == RadarLook.OWN);
        pick(Choice.BACK, R.string.wall_back, R.array.wall_backs, null);
        slider(Choice.LIGHT, R.string.wall_light, null);

        rows.head(R.string.wall_nodes);
        pick(Choice.NAMES, R.string.wall_names, R.array.wall_name_choices, null);
        tick(Choice.LOCKED, R.string.wall_locked, R.string.wall_locked_about, () -> look.is(Choice.NAMES));
        tick(Choice.OLD, R.string.wall_old, R.string.wall_old_about, null);

        rows.head(R.string.wall_motion);
        pick(Choice.MOVE, R.string.wall_move, R.array.wall_moves, null, RadarLook.SWEEP, RadarLook.PULSE, RadarLook.PING, RadarLook.LIVE, RadarLook.STILL);
        rows.note(R.string.wall_live_about, () -> look.live());
        pick(Choice.FADE, R.string.wall_fade, R.array.wall_fades, () -> look.live());
        rows.note(R.string.wall_fade_about, () -> look.fadeMs() > 0);
        rows.note(R.string.wall_show_about, () -> look.moves() && !look.live());
        pick(Choice.SPEED, R.string.wall_speed, R.array.wall_speeds, () -> look.moves() && !look.live());
        pick(Choice.LASTS, R.string.wall_lasts, R.array.wall_times, () -> look.moves() && !look.live());
        rows.note(R.string.wall_lasts_about, () -> look.moves() && look.lastsMs() != Long.MAX_VALUE);
        tick(Choice.SMOOTH, R.string.wall_smooth, R.string.wall_smooth_about, () -> look.moves());
        tick(Choice.ANYWAY, R.string.wall_anyway, R.string.wall_anyway_about, () -> look.moves());

        rows.head(R.string.wall_radar);
        rows.note(R.string.wall_middle_about, () -> true);
        pick(Choice.SIZE, R.string.wall_size, R.array.wall_sizes, null);
        pick(Choice.PLACE, R.string.wall_place, R.array.wall_places, null);
        tick(Choice.RINGS, R.string.wall_rings, 0, null);
        tick(Choice.FAR, R.string.wall_far, 0, null);
        rows.check();
    }

    private void pick(Choice c, int title, int choices, Rule rule, int... values) {
        rows.pick(getString(title), getResources().getStringArray(choices), values, look.get(c), n -> save(c, n), rule);
    }

    private void tick(Choice c, int title, int about, Rule rule) { rows.tick(title, about, look.is(c), n -> save(c, n), rule); }

    private void slider(Choice c, int title, Rule rule) {
        LinearLayout r = rows.row(getString(title), rule);
        SeekBar s = new SeekBar(this);
        s.setMax(c.most - c.least);
        s.setProgress(look.get(c) - c.least);
        s.setContentDescription(getString(title));
        s.setMinimumHeight(rows.dp(48));
        s.setPadding(rows.dp(16), rows.dp(12), rows.dp(16), rows.dp(12));
        if (c == Choice.HUE) {
            int[] all = new int[13];
            for (int i = 0; i < all.length; i++) all[i] = Color.HSVToColor(new float[]{i * 30 % 360, 0.75f, 0.95f});
            GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, all);
            d.setCornerRadius(rows.dp(4));
            d.setSize(-1, rows.dp(8));
            s.setProgressDrawable(d);
            s.setSplitTrack(false);
        }
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int at, boolean byUser) { if (byUser) save(c, at + c.least); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        r.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    // ---- the preview ----

    /** Before the first radio: so that there is something to choose for. */
    private static Radar example() {
        Object[][] all = {{"Hilltop", 1.2, 38.0, true}, {"Ana", 2.1, 205.0, true}, {"Harbor", 3.4, 285.0, true}, {"Club room", 5.0, 120.0, true},
                {"Old mill", 6.8, 335.0, false}, {"Base camp", 8.5, 160.0, true}, {"North ridge", 9.0, 62.0, false}};
        Radar r = new Radar();
        for (Object[] a : all) {
            Radar.Dot d = new Radar.Dot();
            d.key = d.name = (String) a[0];
            d.km = (Double) a[1];
            d.bearing = (Double) a[2];
            d.fresh = (Boolean) a[3];
            r.dots.add(d);
        }
        r.measure();
        r.here = r.linked = true;
        return r;
    }

    /** The part of the screen where the radar is, as the wallpaper draws it, a little smaller. */
    private static final class Preview extends View {
        final RadarScene scene;
        private final int screenW, screenH;
        private RadarLook look;
        private Radar now;
        private boolean runs;
        private final Runnable next = this::invalidate;
        private long since = SystemClock.uptimeMillis(), heard;
        private int who;

        @SuppressWarnings("deprecation")   // the newer way needs Android 11
        Preview(Context c) {
            super(c);
            scene = new RadarScene(c);
            DisplayMetrics m = new DisplayMetrics();
            c.getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m);
            screenW = Math.min(m.widthPixels, m.heightPixels);
            screenH = Math.max(m.widthPixels, m.heightPixels);
            scene.size(screenW, screenH);
        }

        void look(RadarLook l) {
            look = l;
            scene.look(l);
            since = Math.min(since, SystemClock.uptimeMillis() - 1000);   // past the fade
            invalidate();
        }

        /** With the lines of the made-up packets, not the real ones. */
        void radar(Radar r) {
            r.lines.clear();
            if (now != null) r.lines.putAll(now.lines);
            now = r;
            scene.radar(r);
            invalidate();
        }

        void runs(boolean on) { runs = on; invalidate(); }

        @Override
        protected void onDraw(Canvas g) {
            long ms = SystemClock.uptimeMillis() - since;
            boolean moves = runs && look.moves(), live = look.live();
            if (!moves) scene.quiet();
            if (moves && live && SystemClock.uptimeMillis() - heard > 2500) {   // as if the radio heard one after the other
                heard = SystemClock.uptimeMillis();
                scene.heard(new String[]{scene.some(who + 2), scene.some(who++)}, heard);
            }
            float scale = Math.min(0.8f, Math.min(getWidth(), getHeight()) / (float) screenW);   // the largest radar just fits
            g.save();
            g.clipRect(0, 0, getWidth(), getHeight());
            g.translate(getWidth() / 2f - screenW / 2f * scale, getHeight() / 2f - screenH * 0.47f * scale);
            g.scale(scale, scale);
            scene.draw(g, look.turn(ms), moves && !live ? 1 : 0, true, SystemClock.uptimeMillis());
            g.restore();
            removeCallbacks(next);
            if (!moves || getWindowVisibility() != VISIBLE) return;
            if (look.is(Choice.SMOOTH)) postInvalidateOnAnimation(); else postDelayed(next, 50);
        }
    }
}
