// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import app.wadadroid.RadarLook.Choice;

import java.util.ArrayList;
import java.util.List;

/** How the radar wallpaper looks. Every choice shows at once, above and in the wallpaper, and is saved. */
public class RadarSetup extends Activity {
    private LinearLayout list;
    private Preview preview;
    private RadarLook look;
    private boolean changed, shown;
    private final Runnable again = this::nodes;
    private final List<Runnable> rules = new ArrayList<>();   // which rows matter, as things are chosen now

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.wall_setup);
        preview = new Preview(this);
        this.<FrameLayout>findViewById(R.id.preview).addView(preview, 0);
        preview.setContentDescription(getString(R.string.wall_preview));
        list = findViewById(R.id.list);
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
        for (Runnable r : rules) r.run();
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
        list.removeAllViews();
        rules.clear();

        head(R.string.wall_colors);
        colors();
        slider(Choice.HUE, R.string.wall_hue, () -> look.get(Choice.COLOR) == RadarLook.OWN);
        pick(Choice.BACK, R.string.wall_back, R.array.wall_backs, null);
        slider(Choice.LIGHT, R.string.wall_light, null);

        head(R.string.wall_nodes);
        pick(Choice.NAMES, R.string.wall_names, R.array.wall_name_choices, null);
        tick(Choice.LOCKED, R.string.wall_locked, R.string.wall_locked_about, () -> look.is(Choice.NAMES));
        tick(Choice.OLD, R.string.wall_old, R.string.wall_old_about, null);

        head(R.string.wall_motion);
        pick(Choice.MOVE, R.string.wall_move, R.array.wall_moves, null, RadarLook.SWEEP, RadarLook.PULSE, RadarLook.PING, RadarLook.LIVE, RadarLook.STILL);
        note(R.string.wall_live_about, () -> look.live());
        pick(Choice.FADE, R.string.wall_fade, R.array.wall_fades, () -> look.live());
        note(R.string.wall_fade_about, () -> look.fadeMs() > 0);
        note(R.string.wall_show_about, () -> look.moves() && !look.live());
        pick(Choice.SPEED, R.string.wall_speed, R.array.wall_speeds, () -> look.moves() && !look.live());
        pick(Choice.LASTS, R.string.wall_lasts, R.array.wall_times, () -> look.moves() && !look.live());
        note(R.string.wall_lasts_about, () -> look.moves() && look.lastsMs() != Long.MAX_VALUE);
        tick(Choice.SMOOTH, R.string.wall_smooth, R.string.wall_smooth_about, () -> look.moves());
        tick(Choice.ANYWAY, R.string.wall_anyway, R.string.wall_anyway_about, () -> look.moves());

        head(R.string.wall_radar);
        note(R.string.wall_middle_about, () -> true);
        pick(Choice.SIZE, R.string.wall_size, R.array.wall_sizes, null);
        pick(Choice.PLACE, R.string.wall_place, R.array.wall_places, null);
        tick(Choice.RINGS, R.string.wall_rings, 0, null);
        tick(Choice.FAR, R.string.wall_far, 0, null);
        for (Runnable r : rules) r.run();
    }

    interface Rule { boolean matters(); }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView words(CharSequence s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setTextColor(getColor(color));
        return t;
    }

    private void head(int title) {
        TextView t = words(getString(title), 18, R.color.w_accent);
        if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        t.setPadding(0, dp(18), 0, 0);
        list.addView(t);
    }

    /** A title with the control below it. */
    private LinearLayout row(int title, Rule rule) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(10), 0, 0);
        r.addView(words(getString(title), 15, R.color.w_text));
        list.addView(r);
        if (rule != null) rules.add(() -> r.setVisibility(rule.matters() ? View.VISIBLE : View.GONE));
        return r;
    }

    private static final int[] STATES = {android.R.attr.state_checked};

    private Drawable box(int fill, int line, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(dp(line == 0xFFFFFFFF ? 3 : 1), line);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private void note(int text, Rule rule) {
        TextView t = words(getString(text), 13, R.color.w_dim);
        t.setPadding(0, dp(6), 0, 0);
        list.addView(t);
        rules.add(() -> t.setVisibility(rule.matters() ? View.VISIBLE : View.GONE));
    }

    /** values: what the choices are saved as, if that is not their place in the row. */
    private void pick(Choice c, int title, int choices, Rule rule, int... values) {
        LinearLayout r = row(title, rule);
        RadioGroup g = new Choices(this, dp(6));
        String[] all = getResources().getStringArray(choices);
        g.setContentDescription(getString(title));
        for (int i = 0; i < all.length; i++) {
            RadioButton b = new RadioButton(this);
            b.setId(View.generateViewId());
            b.setText(all[i]);
            b.setButtonDrawable(null);
            b.setGravity(Gravity.CENTER);
            b.setMinHeight(dp(48));
            b.setPadding(dp(4), dp(4), dp(4), dp(4));
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            b.setTextColor(new ColorStateList(new int[][]{STATES, {}}, new int[]{0xFF001A17, getColor(R.color.w_text)}));
            StateListDrawable d = new StateListDrawable();
            d.addState(STATES, box(getColor(R.color.w_accent), getColor(R.color.w_accent), 10));
            d.addState(new int[0], box(0x14FFFFFF, 0x33FFFFFF, 10));
            b.setBackground(d);
            g.addView(b);
            int value = values.length > 0 ? values[i] : i;
            if (look.get(c) == value) b.setChecked(true);
            b.setOnCheckedChangeListener((x, on) -> { if (on) save(c, value); });
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(6);
        r.addView(g, p);
    }

    /** Next to each other, or below each other where a word would not fit. */
    private static final class Choices extends RadioGroup {
        private final int gap;

        Choices(Context c, int gap) { super(c); this.gap = gap; }

        @Override
        protected void onMeasure(int w, int h) {
            int n = getChildCount(), room = (MeasureSpec.getSize(w) - gap * (n - 1)) / Math.max(1, n);
            boolean below = false;
            for (int i = 0; i < n; i++) {
                TextView t = (TextView) getChildAt(i);
                for (String word : t.getText().toString().split(" ")) below |= Math.ceil(t.getPaint().measureText(word)) + t.getPaddingLeft() + t.getPaddingRight() > room;
            }
            setOrientation(below ? VERTICAL : HORIZONTAL);
            for (int i = 0; i < n; i++) {
                LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) getChildAt(i).getLayoutParams();
                p.width = below ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
                p.height = below ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
                p.weight = below ? 0 : 1;
                p.topMargin = below && i > 0 ? gap : 0;
                p.setMarginEnd(below || i == n - 1 ? 0 : gap);
                p.resolveLayoutDirection(getLayoutDirection());   // Android has done that already, with the old margins
            }
            super.onMeasure(w, h);
        }
    }

    private void tick(Choice c, int title, int about, Rule rule) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(6), 0, 0);
        Switch s = new Switch(this);
        s.setText(title);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        s.setTextColor(getColor(R.color.w_text));
        s.setMinHeight(dp(48));
        s.setChecked(look.is(c));
        s.setOnCheckedChangeListener((x, on) -> save(c, on ? 1 : 0));
        r.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (about != 0) r.addView(words(getString(about), 13, R.color.w_dim));
        list.addView(r);
        if (rule != null) rules.add(() -> r.setVisibility(rule.matters() ? View.VISIBLE : View.GONE));
    }

    private void slider(Choice c, int title, Rule rule) {
        LinearLayout r = row(title, rule);
        SeekBar s = new SeekBar(this);
        s.setMax(c.most - c.least);
        s.setProgress(look.get(c) - c.least);
        s.setContentDescription(getString(title));
        s.setMinimumHeight(dp(48));
        s.setPadding(dp(16), dp(12), dp(16), dp(12));
        if (c == Choice.HUE) {
            int[] all = new int[13];
            for (int i = 0; i < all.length; i++) all[i] = Color.HSVToColor(new float[]{i * 30 % 360, 0.75f, 0.95f});
            GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, all);
            d.setCornerRadius(dp(4));
            d.setSize(-1, dp(8));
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

    private void colors() {
        LinearLayout r = row(R.string.wall_color, null);
        TextView title = (TextView) r.getChildAt(0);
        String[] names = getResources().getStringArray(R.array.wall_color_names);
        rules.add(() -> title.setText(getString(R.string.wall_color_is, names[look.get(Choice.COLOR)])));
        RadioGroup g = new RadioGroup(this);
        g.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < names.length; i++) {
            if (i == RadarLook.PHONE && Build.VERSION.SDK_INT < 31) continue;
            RadioButton b = new RadioButton(this);
            b.setId(View.generateViewId());
            b.setContentDescription(names[i]);
            b.setTooltipText(names[i]);
            b.setButtonDrawable(null);
            StateListDrawable d = new StateListDrawable();
            d.addState(STATES, swatch(i, 0xFFFFFFFF));
            d.addState(new int[0], swatch(i, 0x33FFFFFF));
            b.setBackground(d);
            if (i >= RadarLook.PHONE) {   // these two are no fixed color: say what they are
                b.setText(i == RadarLook.PHONE ? R.string.wall_from_phone : R.string.wall_own);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                b.setTextColor(getColor(R.color.w_text));
                b.setPadding(dp(14), 0, dp(14), 0);
            }
            b.setGravity(Gravity.CENTER);
            b.setMinWidth(dp(48));
            b.setMinHeight(dp(48));
            RadioGroup.LayoutParams p = new RadioGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48));
            p.setMarginEnd(dp(8));
            g.addView(b, p);
            if (look.get(Choice.COLOR) == i) b.setChecked(true);
            int value = i;
            b.setOnCheckedChangeListener((x, on) -> { if (on) save(Choice.COLOR, value); });
        }
        HorizontalScrollView all = new HorizontalScrollView(this);
        all.setHorizontalScrollBarEnabled(false);
        all.setFadingEdgeLength(dp(24));
        all.setHorizontalFadingEdgeEnabled(true);   // there is more to the right
        all.addView(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(6);
        r.addView(all, p);
    }

    /** The color with a dot of the one its nodes have; words need no color. */
    private Drawable swatch(int i, int line) {
        if (i >= RadarLook.PHONE) return box(0x14FFFFFF, line, 24);
        LayerDrawable d = new LayerDrawable(new Drawable[]{box(0xFF000000 | RadarLook.COLORS[i][0], line, 24), box(0xFF000000 | RadarLook.COLORS[i][1], 0x66000000, 6)});
        int in = dp(18);
        d.setLayerInset(1, in, in, in, in);
        return d;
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
