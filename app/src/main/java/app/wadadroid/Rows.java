// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** The rows of a screen with settings, one below the other: for the wallpaper and for the widgets. */
final class Rows {
    interface Rule { boolean matters(); }

    private static final int[] STATES = {android.R.attr.state_checked};
    private final Activity a;
    private final LinearLayout list;
    private final List<Runnable> rules = new ArrayList<>();   // which rows matter, as things are chosen now

    Rows(Activity a, LinearLayout list) { this.a = a; this.list = list; }

    void clear() {
        list.removeAllViews();
        rules.clear();
    }

    /** Something was chosen, or all rows are there now. */
    void check() { for (Runnable r : rules) r.run(); }

    int dp(float v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private TextView words(CharSequence s, int size, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setTextColor(a.getColor(color));
        return t;
    }

    /** A line that is not part of the list around it. */
    static TextView heading(Activity a) {
        TextView t = new TextView(a);
        float dp = a.getResources().getDisplayMetrics().density;
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(a.getColor(R.color.w_accent));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(Math.round(48 * dp));
        t.setPadding(Math.round(16 * dp), 0, Math.round(16 * dp), 0);
        return t;
    }

    private void only(View v, Rule rule) { if (rule != null) rules.add(() -> v.setVisibility(rule.matters() ? View.VISIBLE : View.GONE)); }

    void head(int title) {
        TextView t = words(a.getString(title), 18, R.color.w_accent);
        if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        t.setPadding(0, dp(18), 0, 0);
        list.addView(t);
    }

    /** A title with the control below it. */
    LinearLayout row(CharSequence title, Rule rule) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(10), 0, 0);
        r.addView(words(title, 15, R.color.w_text));
        list.addView(r);
        only(r, rule);
        return r;
    }

    void note(int text, Rule rule) {
        TextView t = words(a.getString(text), 13, R.color.w_dim);
        t.setPadding(0, dp(6), 0, 0);
        list.addView(t);
        only(t, rule);
    }

    private Drawable box(int fill, int line, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(dp(line == 0xFFFFFFFF ? 3 : 1), line);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private static LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = top;
        return p;
    }

    /** values: what the choices are saved as, if that is not their place in the row. */
    void pick(CharSequence title, String[] all, int[] values, int now, IntConsumer save, Rule rule) {
        LinearLayout r = row(title, rule);
        RadioGroup g = new Choices(a, dp(6));
        g.setContentDescription(title);
        for (int i = 0; i < all.length; i++) {
            RadioButton b = new RadioButton(a);
            b.setId(View.generateViewId());
            b.setText(all[i]);
            b.setButtonDrawable(null);
            b.setGravity(Gravity.CENTER);
            b.setMinHeight(dp(48));
            b.setPadding(dp(4), dp(4), dp(4), dp(4));
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            b.setTextColor(new ColorStateList(new int[][]{STATES, {}}, new int[]{0xFF001A17, a.getColor(R.color.w_text)}));
            StateListDrawable d = new StateListDrawable();
            d.addState(STATES, box(a.getColor(R.color.w_accent), a.getColor(R.color.w_accent), 10));
            d.addState(new int[0], box(0x14FFFFFF, 0x33FFFFFF, 10));
            b.setBackground(d);
            g.addView(b);
            int value = values != null && values.length > 0 ? values[i] : i;
            if (now == value) b.setChecked(true);
            b.setOnCheckedChangeListener((x, on) -> { if (on) save.accept(value); });
        }
        r.addView(g, wide(dp(6)));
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

    void tick(int title, int about, boolean now, IntConsumer save, Rule rule) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(6), 0, 0);
        Switch s = new Switch(a);
        s.setText(title);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        s.setTextColor(a.getColor(R.color.w_text));
        s.setMinHeight(dp(48));
        s.setChecked(now);
        s.setOnCheckedChangeListener((x, on) -> save.accept(on ? 1 : 0));
        r.addView(s, wide(0));
        if (about != 0) r.addView(words(a.getString(about), 13, R.color.w_dim));
        list.addView(r);
        only(r, rule);
    }

    /** The colors of {@link RadarLook}, the first ones of them. is: the one that is chosen, for the title. */
    void colors(int allNames, int most, int now, IntSupplier is, IntConsumer save) {
        LinearLayout r = row(a.getString(R.string.wall_color), null);
        TextView title = (TextView) r.getChildAt(0);
        String[] names = a.getResources().getStringArray(allNames);
        rules.add(() -> title.setText(a.getString(R.string.wall_color_is, names[is.getAsInt()])));
        RadioGroup g = new RadioGroup(a);
        g.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < most; i++) {
            if (i == RadarLook.PHONE && Build.VERSION.SDK_INT < 31) continue;
            RadioButton b = new RadioButton(a);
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
                b.setTextColor(a.getColor(R.color.w_text));
                b.setPadding(dp(14), 0, dp(14), 0);
            }
            b.setGravity(Gravity.CENTER);
            b.setMinWidth(dp(48));
            b.setMinHeight(dp(48));
            RadioGroup.LayoutParams p = new RadioGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48));
            p.setMarginEnd(dp(8));
            g.addView(b, p);
            if (now == i) b.setChecked(true);
            int value = i;
            b.setOnCheckedChangeListener((x, on) -> { if (on) save.accept(value); });
        }
        HorizontalScrollView all = new HorizontalScrollView(a);
        all.setHorizontalScrollBarEnabled(false);
        all.setFadingEdgeLength(dp(24));
        all.setHorizontalFadingEdgeEnabled(true);   // there is more to the right
        all.addView(g);
        r.addView(all, wide(dp(6)));
    }

    /** The color with a dot of the one its nodes have; words need no color. */
    private Drawable swatch(int i, int line) {
        if (i >= RadarLook.PHONE) return box(0x14FFFFFF, line, 24);
        LayerDrawable d = new LayerDrawable(new Drawable[]{box(0xFF000000 | RadarLook.COLORS[i][0], line, 24), box(0xFF000000 | RadarLook.COLORS[i][1], 0x66000000, 6)});
        int in = dp(18);
        d.setLayerInset(1, in, in, in, in);
        return d;
    }
}
