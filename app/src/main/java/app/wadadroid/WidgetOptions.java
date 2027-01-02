// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;

import app.wadadroid.WidgetLook.Choice;

/** The rows of a setup screen for what {@link WidgetLook} holds. Nothing is saved before {@link #save}. */
final class WidgetOptions {
    private final Activity a;
    private final WidgetBase kind;
    private final int id;
    private final Rows rows;
    private WidgetLook look;

    /** state: as from {@link #keep}, or null. */
    WidgetOptions(Activity a, LinearLayout list, WidgetBase kind, int id, Bundle state) {
        this.a = a;
        this.kind = kind;
        this.id = id;
        rows = new Rows(a, list);
        look = WidgetKit.look(a, id);
        if (state != null) for (Choice c : Choice.values()) look = look.with(c, state.getInt(c.key(id), look.get(c)));
        build();
    }

    void keep(Bundle state) { for (Choice c : Choice.values()) state.putInt(c.key(id), look.get(c)); }

    void usual() {
        look = WidgetLook.USUAL;
        build();
    }

    void save() {
        SharedPreferences.Editor e = WidgetKit.prefs(a).edit();
        for (Choice c : Choice.values()) if (look.is(c)) e.putInt(c.key(id), look.get(c)); else e.remove(c.key(id));
        e.apply();
    }

    private void build() {
        rows.clear();
        for (Choice c : kind.choices()) add(c);
        rows.check();
    }

    private void set(Choice c, int value) {
        look = look.with(c, value);
        if (c == Choice.UNITS) build();   // the range is given in them
        else rows.check();
    }

    private void add(Choice c) {
        switch (c) {
            case COLOR: rows.colors(R.array.wall_color_names, RadarLook.PHONE + 1, look.get(c), () -> look.get(c), n -> set(c, n)); break;
            case BACK: pick(c, R.string.wl_back, R.array.wl_backs); break;
            case KINDS: pick(c, R.string.wl_kinds, R.array.wl_kind_choices); break;
            case HEARD: pick(c, R.string.wl_heard, R.array.wl_heard_choices, 1, 2, 3, 0); break;
            case SINCE: pick(c, R.string.wl_heard, R.array.wl_since_choices, 1, 2, 0, 3); break;
            case RANGE:
                String[] far = new String[WidgetLook.RANGES.length];
                for (int i = 0; i < far.length; i++) far[i] = i == 0 ? a.getString(R.string.wl_auto) : String.valueOf(WidgetLook.RANGES[i]);
                rows.pick(a.getString(R.string.wl_range, look.miles(RadarWidget.miles()) ? "mi" : "km"), far, null, look.get(c), n -> set(c, n), null);
                break;
            case LINES:
                pick(c, R.string.wl_lines, R.array.wl_line_choices);
                rows.note(R.string.wl_lines_about, () -> look.is(c));
                break;
            case UNITS: pick(c, R.string.wl_units, R.array.wl_unit_choices); break;
            case ORDER: pick(c, R.string.wl_order, R.array.wl_orders); break;
            case HOURS: pick(c, R.string.wl_period, R.array.wl_hours, 1, 2, 0, 3); break;
            case DAYS: pick(c, R.string.wl_period, R.array.wl_days, 1, 2, 0); break;
            case CHATS: pick(c, R.string.wl_chats, R.array.wl_chat_choices); break;
            case DIRECT: rows.tick(R.string.wl_direct, 0, look.is(c), n -> set(c, n), null); break;
            case FAR: rows.tick(R.string.wl_far, R.string.wl_far_about, look.is(c), n -> set(c, n), null); break;
            case VOLTS: rows.tick(R.string.wl_volts, 0, look.is(c), n -> set(c, n), null); break;
        }
    }

    private void pick(Choice c, int title, int choices, int... values) {
        rows.pick(a.getString(title), a.getResources().getStringArray(choices), values, look.get(c), n -> set(c, n), null);
    }
}
