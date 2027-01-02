// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.animation.ValueAnimator;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/** What a widget shows, with room for all of it. Chosen in the widget's own settings; without a widget everything is as usual. */
public class PageScreen extends Screen {
    enum Page {
        RADAR(new RadarWidget()), HEARD(new HeardWidget()), SIGNAL(new SignalWidget()), NODE(new NodeWidget()), STATUS(new StatusWidget()),
        BATTERY(new BatteryWidget()), TRAFFIC(new TrafficWidget()), WEATHER(new WeatherWidget());
        final WidgetBase of;
        Page(WidgetBase of) { this.of = of; }
    }

    private static final long HOUR = 3600000L, DAY = 24 * HOUR;

    private static final class Item {
        int icon;
        String name = "", text = "", value = "", node = "";   // node: whose page a tap opens
        Bitmap bars;
    }

    /** Worked out on the store's thread. */
    private static final class Model {
        String title = "", big = "", words = "", from = "", chat = "";
        final List<Item> items = new ArrayList<>();
        Bitmap chart;
        String said = "";
        Radar radar;
        RemoteViews view;
        boolean low;           // it has no days and hours to show

        Item add(int icon, String name, String text, String value) {
            Item i = new Item();
            i.icon = icon;
            i.name = name;
            i.text = text;
            i.value = value;
            items.add(i);
            return i;
        }
    }

    private static volatile RadarView live;   // the radar on the screen, if there is one

    /** Does one want to know of every packet that the radio hears? */
    static boolean listens() { return live != null; }

    static void heard(String[] trail) {
        RadarView v = live;
        if (v != null) v.post(() -> v.heard(trail));
    }

    private Page page = Page.HEARD;
    private int widget;
    private String node = "";
    private Model model = new Model();
    private View head;
    private RadarView radar;
    private final BaseAdapter rows = new BaseAdapter() {
        @Override public int getCount() { return model.items.size(); }
        @Override public Object getItem(int i) { return model.items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return !model.items.get(i).node.isEmpty(); }

        @Override
        public View getView(int i, View old, ViewGroup in) {
            View v = old != null ? old : getLayoutInflater().inflate(R.layout.chat_row, in, false);
            Item x = model.items.get(i);
            ImageView icon = v.findViewById(R.id.icon), bars = v.findViewById(R.id.bars);
            icon.setVisibility(x.icon == 0 ? View.GONE : View.VISIBLE);
            if (x.icon != 0) icon.setImageResource(x.icon);
            bars.setVisibility(x.bars == null ? View.GONE : View.VISIBLE);
            bars.setImageBitmap(x.bars);
            ChatsScreen.put(v, R.id.name, x.name);
            ChatsScreen.put(v, R.id.text, x.text);
            ChatsScreen.put(v, R.id.time, x.value);
            v.findViewById(R.id.unread).setVisibility(View.GONE);
            return v;
        }
    };

    private static Intent intent(Context c, Page p, int widget, String node) {
        return new Intent(c, PageScreen.class).setData(new Uri.Builder().scheme("page").authority(p.name()).appendPath(String.valueOf(widget)).appendPath(node).build());
    }

    /** For a tap on a widget. */
    static PendingIntent open(Context c, Page p, int widget) {
        return PendingIntent.getActivity(c, 23, intent(c, p, widget, p == Page.NODE ? NodeWidget.node(c, widget) : "").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri u = getIntent().getData();
        List<String> parts = u == null ? Collections.emptyList() : u.getPathSegments();
        try {
            page = Page.valueOf(u.getAuthority());
            widget = Integer.parseInt(parts.get(0));
        } catch (RuntimeException e) { finish(); return; }
        if (parts.size() > 1) node = parts.get(1);
        build(R.layout.page);
        title(getString(page.of.title()));
        ListView list = findViewById(R.id.list);
        head = getLayoutInflater().inflate(R.layout.page_head, list, false);
        list.addHeaderView(head, null, false);
        list.setAdapter(rows);
        list.setOnItemClickListener((l, v, i, id) -> { if (i > 0 && !model.items.get(i - 1).node.isEmpty()) startActivity(intent(this, Page.NODE, 0, model.items.get(i - 1).node)); });
        if (WeatherSetup.isOurs(this, widget, page.of.getClass()))
            extra(R.drawable.s_settings, R.string.p_settings, () -> startActivity(WidgetKit.setup(this, page.of.setup(), widget)));
        if (page == Page.RADAR) {
            radar = new RadarView(this);
            head.<FrameLayout>findViewById(R.id.picture).addView(radar);
        }
    }

    @Override protected void onStart() { super.onStart(); if (radar != null) { live = radar; radar.runs(true); } }
    @Override protected void onStop() { if (radar != null) { if (live == radar) live = null; radar.runs(false); } super.onStop(); }

    @Override
    void refresh() {
        int wide = getResources().getDisplayMetrics().widthPixels;
        MeshStore.get(this).work(() -> {
            MeshData d = MeshStore.get(this).latest();
            Model m = new Model();
            WidgetLook look = WidgetKit.look(this, widget);
            work(m, d, look, wide);
            String asOf = WidgetKit.asOf(this, d.lastData);
            runOnUiThread(() -> { if (isShown()) show(m, look, asOf); });
        });
    }

    private void show(Model m, WidgetLook look, String asOf) {
        model = m;
        title(m.title.isEmpty() ? getString(page.of.title()) : m.title);
        sub(asOf.isEmpty() || page == Page.WEATHER ? link() : MeshStore.linked() ? getString(R.string.w_connected, asOf) : asOf);
        ChatsScreen.put(head, R.id.big, m.big);
        ChatsScreen.put(head, R.id.words, m.words);
        ImageView chart = head.findViewById(R.id.chart);
        chart.setVisibility(m.chart == null ? View.GONE : View.VISIBLE);
        chart.setImageBitmap(m.chart);
        chart.setContentDescription(m.said);
        head.findViewById(R.id.axis).setVisibility(m.chart == null ? View.GONE : View.VISIBLE);
        ChatsScreen.put(head, R.id.from, m.from);
        Button act = head.findViewById(R.id.act);
        act.setVisibility(m.chat.isEmpty() ? View.GONE : View.VISIBLE);
        act.setText(R.string.p_open_chat);
        act.setOnClickListener(v -> startActivity(ChatScreen.intent(this, m.chat)));
        if (radar != null) {
            radar.setVisibility(m.radar == null || m.radar.dots.isEmpty() ? View.GONE : View.VISIBLE);
            if (m.radar != null) radar.show(m.radar, look.get(Choice.COLOR));
        }
        if (m.view != null) {
            FrameLayout in = head.findViewById(R.id.picture);
            in.removeAllViews();
            View v = m.view.apply(this, in);
            v.setOnClickListener(null);   // on the home screen it opens this page
            v.setClickable(false);
            in.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round((m.low ? 110 : 300) * WidgetKit.textScale(this) * getResources().getDisplayMetrics().density)));
        }
        rows.notifyDataSetChanged();
    }

    // ---- on the store's thread ----

    private void work(Model m, MeshData d, WidgetLook look, int wide) {
        if (d.key.isEmpty() && page != Page.WEATHER) { m.words = getString(R.string.w_open); return; }
        long now = System.currentTimeMillis();
        Here here = Here.of(this, d);
        boolean miles = look.miles(RadarWidget.miles());
        switch (page) {
            case RADAR: radar(m, d, look, here, now, miles); break;
            case HEARD: {
                for (MeshData.Node n : d.byTime())
                    if (look.wants(n) && !(look.is(Choice.DIRECT) && n.hops != 0)) node(m, n, here, miles, WidgetKit.time(this, n.heard));
                if (m.items.isEmpty()) m.words = getString(d.byTime().isEmpty() ? R.string.w_nothing_heard : R.string.w_none_match);
                break;
            }
            case SIGNAL: signal(m, d, look, now); break;
            case NODE: one(m, d, here, miles); break;
            case STATUS: status(m, d, now); break;
            case BATTERY: battery(m, d, look, wide); break;
            case TRAFFIC: traffic(m, d, look, wide, now); break;
            case WEATHER: {
                m.view = WeatherWidget.page(this, widget, d);
                WeatherChoice w = Weather.choice(this, widget);
                m.low = w == null || !w.internet;
                break;
            }
        }
    }

    private Item node(Model m, MeshData.Node n, Here here, boolean miles, String value) {
        String way = ListLook.way(this, n), far = n.placed() && here.at != null ? RadarWidget.distance(Radar.kmAndBearing(here.at[0], here.at[1], n)[0], miles) : "";
        Item i = m.add(ListLook.icon(n.type), MeshData.nameOf(n), way.isEmpty() || far.isEmpty() ? way + far : way + " \u00b7 " + far, value);
        i.node = n.key;
        return i;
    }

    private void radar(Model m, MeshData d, WidgetLook look, Here here, long now, boolean miles) {
        Radar r = Radar.of(d, now, here.at != null ? here.at : MapWidget.middle(d), look, look.rangeKm(RadarWidget.miles()));
        r.here = here.at != null;
        r.linked = MeshStore.linked();
        m.radar = r;
        String count = getResources().getQuantityString(R.plurals.w_nodes, r.nodes, r.nodes);
        m.words = count + (r.dots.isEmpty() ? "" : " \u00b7 " + getString(R.string.w_ring, RadarWidget.distance(r.reach(), miles)))
                + (r.unplaced > 0 ? " \u00b7 " + getString(R.string.w_unplaced, r.unplaced) : "")
                + (r.nodes == 0 || r.here ? here.phone ? "\n" + getString(R.string.w_around_phone) : "" : "\n" + getString(r.unplaced < r.nodes ? R.string.w_no_position : R.string.w_none_placed));
        Set<String> there = new HashSet<>();
        for (Radar.Dot p : r.dots) {
            there.add(p.key);
            MeshData.Node n = d.nodes.get(p.key);
            Item i = m.add(ListLook.icon(n.type), p.name, heard(n), r.here ? RadarWidget.distance(p.km, miles) + " " + getString(NodeWidget.wind(p.bearing)) : "");
            i.node = p.key;
        }
        for (MeshData.Node n : d.byTime()) {
            if (there.contains(n.key) || n.placed() || !look.wants(n) || d.knownAt(now) - n.heard > look.heardMs()) continue;
            Item i = m.add(ListLook.icon(n.type), MeshData.nameOf(n), heard(n), getString(R.string.p_no_place));
            i.node = n.key;
        }
    }

    private String heard(MeshData.Node n) { return n.heard == 0 ? getString(R.string.w_never_heard) : getString(R.string.w_heard_at, WidgetKit.time(this, n.heard)); }

    private void signal(Model m, MeshData d, WidgetLook look, long now) {
        Bitmap[] bars = ListLook.bars(this, WidgetKit.colors(this, look)[0]);
        List<MeshData.Node> all = d.bySignal(d.knownAt(now) - look.sinceMs());
        all.removeIf(n -> !look.wants(n));
        if (look.get(Choice.ORDER) == WidgetLook.WEAKEST) Collections.reverse(all);
        if (look.get(Choice.ORDER) == WidgetLook.NEWEST) all.sort((a, b) -> Long.compare(b.heard, a.heard));
        for (MeshData.Node n : all) {
            Item i = m.add(ListLook.icon(n.type), MeshData.nameOf(n), heard(n), String.format(Locale.getDefault(), "%+.1f dB", n.snr));
            i.bars = bars[ListLook.level(n.snr)];
            i.node = n.key;
        }
        m.words = getString(!all.isEmpty() ? R.string.w_signal_about : look.picks() || look.is(Choice.SINCE) ? R.string.w_none_match : R.string.w_no_direct);
    }

    private void one(Model m, MeshData d, Here here, boolean miles) {
        MeshData.Node n = d.nodes.get(node);
        if (n == null) { m.title = WidgetKit.prefs(this).getString("node name " + widget, ""); m.words = getString(R.string.w_node_gone); return; }
        m.title = MeshData.nameOf(n);
        m.add(ListLook.icon(n.type), getString(R.string.p_type), getString(ListLook.kind(n.type)), "");
        m.add(0, getString(R.string.p_heard), n.heard == 0 ? getString(R.string.w_never_heard) : WidgetKit.time(this, n.heard), "");
        if (n.hops != MeshData.UNKNOWN) m.add(0, getString(R.string.p_way), ListLook.way(this, n), "");
        if (!Float.isNaN(n.snr)) m.add(0, getString(R.string.p_signal), String.format(Locale.getDefault(), "%+.1f dB", n.snr), "");
        m.add(0, getString(R.string.p_where), n.placed() && here.at == null ? getString(R.string.w_no_position) : NodeWidget.where(this, here, n, miles), "");
        if (n.placed()) m.add(0, getString(R.string.p_position), String.format(Locale.ROOT, "%.5f, %.5f", n.lat / 1e6, n.lon / 1e6), "");
        m.add(0, getString(R.string.p_key), n.key.substring(0, Math.min(16, n.key.length())), "");
        if (n.contact && (n.type == MeshData.CHAT || n.type == MeshData.ROOM)) m.chat = "p:" + n.key.substring(0, 12);
    }

    private void status(Model m, MeshData d, long now) {
        m.title = d.name;
        if (d.batteryPercent() >= 0) m.add(0, getString(R.string.p_battery), getString(R.string.w_battery, d.batteryPercent(), volts(d.millivolts)) + " \u00b7 " + WidgetKit.time(this, d.batteryAt), "");
        int n = d.heardSince(d.knownAt(now) - DAY);
        m.add(0, getString(R.string.p_nodes), String.valueOf(n), "");
        if (d.freqKhz > 0) m.add(0, getString(R.string.p_radio), String.format(Locale.getDefault(), "%.3f MHz, %s kHz, SF%d, CR%d", d.freqKhz / 1000.0,
                new java.text.DecimalFormat("0.##").format(d.bandwidthHz / 1000.0), d.sf, d.cr), "");
        if (d.power != 0) m.add(0, getString(R.string.p_power), d.power + " dBm", "");
        if (!d.board.isEmpty()) m.add(0, getString(R.string.p_board), d.board, "");
        if (!d.firmware.isEmpty()) m.add(0, getString(R.string.p_firmware), d.firmware, "");
        m.add(0, getString(R.string.p_position), d.lat == 0 && d.lon == 0 ? getString(R.string.p_no_place) : String.format(Locale.ROOT, "%.5f, %.5f", d.lat / 1e6, d.lon / 1e6), "");
    }

    private static String volts(int mv) { return String.format(Locale.getDefault(), "%.2f", mv / 1000.0); }

    private void battery(Model m, MeshData d, WidgetLook look, int wide) {
        float dp = getResources().getDisplayMetrics().density;
        int percent = d.batteryPercent(), days = look.days();
        if (percent < 0) { m.words = getString(R.string.w_no_battery); return; }
        m.big = percent + "%";
        m.words = volts(d.millivolts) + " V \u00b7 " + WidgetKit.time(this, d.batteryAt);
        m.said = getString(R.string.w_power_about);
        long end = d.battery.isEmpty() ? 0 : d.battery.get(d.battery.size() - 1)[0];
        if (d.battery.stream().filter(r -> end - r[0] <= days * DAY).count() >= 3) {
            m.chart = BatteryWidget.picture(d, Math.max(100, wide - Math.round(32 * dp)), Math.round(200 * dp), dp, WidgetKit.colors(this, look)[0], days * DAY);
            m.from = days == 1 ? getString(R.string.w_last_day) : getString(R.string.w_last_days, days);
        }
        TreeMap<String, long[]> byDay = new TreeMap<>(Collections.reverseOrder());   // lowest, highest, when
        for (long[] r : d.battery) {
            long[] x = byDay.computeIfAbsent(DateFormat.format("yyyy-MM-dd", r[0]).toString(), k -> new long[]{r[1], r[1], r[0]});
            x[0] = Math.min(x[0], r[1]);
            x[1] = Math.max(x[1], r[1]);
        }
        for (long[] x : byDay.values())
            m.add(0, DateUtils.formatDateTime(this, x[2], DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_ALL), "",
                    x[0] == x[1] ? volts((int) x[0]) + " V" : getString(R.string.p_low_high, volts((int) x[0]), volts((int) x[1])) + " V");
    }

    private void traffic(Model m, MeshData d, WidgetLook look, int wide, long ms) {
        float dp = getResources().getDisplayMetrics().density;
        long now = ms / HOUR;
        int hours = look.hours(), sum = 0, most = 0, listened = 0;
        int[] bars = new int[hours];
        for (int i = 0; i < hours; i++) {
            Integer n = d.traffic.get(now - hours + 1 + i);
            bars[i] = n == null ? -1 : n;
            if (n == null) continue;
            listened++;
            sum += n;
            most = Math.max(most, n);
        }
        if (listened == 0) { m.words = getString(R.string.w_no_traffic, hours); return; }
        m.big = getResources().getQuantityString(R.plurals.w_packets, sum, sum, hours);
        m.words = (most == 0 ? "" : getString(R.string.w_busiest, most) + "\n") + getResources().getQuantityString(R.plurals.w_listened, listened, listened, hours);
        m.said = m.big;
        m.chart = TrafficWidget.picture(bars, Math.max(1, most), Math.max(100, wide - Math.round(32 * dp)), Math.round(200 * dp), dp, WidgetKit.colors(this, look)[0]);
        m.from = getString(R.string.w_hours_ago, hours);
        for (int i = hours - 1; i >= 0; i--) {
            long at = (now - hours + 1 + i) * HOUR;
            m.add(0, DateUtils.formatDateRange(this, at, at + HOUR, DateUtils.FORMAT_SHOW_TIME), "", bars[i] < 0 ? getString(R.string.p_not_listening) : String.valueOf(bars[i]));
        }
    }

    // ---- the radar ----

    /** As the wallpaper draws it, with the lines of the last hour, and each packet as the radio hears it. */
    private static final class RadarView extends View {
        private static final int FRAME_MS = 33;
        private final RadarScene scene;
        private final Runnable next = this::invalidate;
        private RadarLook look = RadarLook.page(0);
        private int color = -1;
        private boolean runs;

        RadarView(Context c) { super(c); scene = new RadarScene(c); }

        void show(Radar r, int newColor) {
            if (color != newColor) { color = newColor; look = RadarLook.page(color); scene.look(look); }
            scene.radar(r);
            setContentDescription(getResources().getString(R.string.w_radar) + ". " + getResources().getQuantityString(R.plurals.w_nodes, r.nodes, r.nodes));
            invalidate();
        }

        void heard(String[] trail) { if (runs) { scene.heard(trail, SystemClock.uptimeMillis()); invalidate(); } }

        /** Still if the user has turned animations off; the battery saver does that too, but somebody opened this to look at it. */
        void runs(boolean on) {
            runs = on && (ValueAnimator.areAnimatorsEnabled() || getContext().getSystemService(PowerManager.class).isPowerSaveMode());
            if (!runs) { scene.quiet(); removeCallbacks(next); }
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            int side = MeasureSpec.getSize(w), most = Math.round(getResources().getDisplayMetrics().heightPixels * 0.62f);
            setMeasuredDimension(side, Math.min(side, most));
        }

        @Override protected void onSizeChanged(int w, int h, int was, int wasHigh) { scene.size(w, h); }

        @Override
        protected void onDraw(Canvas g) {
            long now = SystemClock.uptimeMillis();
            g.save();
            g.clipRect(0, 0, getWidth(), getHeight());
            scene.draw(g, look.turn(now), runs ? 1 : 0, true, now);
            g.restore();
            scene.rings(now);   // forgets the old ones
            removeCallbacks(next);
            if (runs && isShown()) postDelayed(next, FRAME_MS);
        }
    }
}