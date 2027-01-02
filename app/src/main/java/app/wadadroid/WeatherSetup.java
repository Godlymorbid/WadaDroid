// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.Manifest;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.Build;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/** Where a weather widget gets its weather. Nothing is sent before the user asks for a place. */
public class WeatherSetup extends Activity {
    private static final int ASK = 1;
    private static final long DAY = 86400000L;

    private int id;
    private WeatherChoice w;
    private boolean placed;
    private int asked;   // bumped by every new question and choice: a late answer never replaces what was chosen since
    private MeshData mesh;
    private WidgetOptions options;
    private final List<String> channels = new ArrayList<>();   // as in the list; the first is "" for any

    private CheckBox heard, internet;
    private Spinner channel;
    private RadioButton us;
    private TextView place, note;
    private EditText search;
    private LinearLayout found;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        Intent result = new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        if (!isOurs(this, id, WeatherWidget.class)) { setResult(RESULT_CANCELED, result); finish(); return; }
        setResult(RESULT_OK, result);   // leaving with Back keeps the widget: a tap on it comes back here
        setContentView(R.layout.weather_setup);
        heard = findViewById(R.id.heard);
        internet = findViewById(R.id.internet);
        channel = findViewById(R.id.channel);
        us = findViewById(R.id.us);
        place = findViewById(R.id.place);
        note = findViewById(R.id.note);
        search = findViewById(R.id.search);
        found = findViewById(R.id.found);

        options = new WidgetOptions(this, findViewById(R.id.options), new WeatherWidget(), id, state);
        mesh = MeshStore.read(this);
        w = Weather.choice(this, id);
        boolean first = w == null;
        if (first) {
            w = new WeatherChoice();
            w.heard = true;   // costs nothing and needs no place
            w.us = WeatherChoice.usualUs(Locale.getDefault());
        }
        placed = w.internet;
        heard.setChecked(w.heard);
        internet.setChecked(w.internet);
        us.setChecked(w.us);
        this.<RadioButton>findViewById(R.id.metric).setChecked(!w.us);
        fillChannels();
        for (int t : new int[]{R.id.credit, R.id.credit_places}) this.<TextView>findViewById(t).setMovementMethod(LinkMovementMethod.getInstance());

        heard.setOnCheckedChangeListener((b, on) -> show());
        internet.setOnCheckedChangeListener((b, on) -> show());
        findViewById(R.id.phone).setOnClickListener(v -> phone());
        Button radio = findViewById(R.id.radio);
        radio.setEnabled(mesh.lat != 0 || mesh.lon != 0);
        radio.setOnClickListener(v -> take(mesh.lat / 1e6, mesh.lon / 1e6, mesh.name.isEmpty() ? getString(R.string.ws_radio) : mesh.name));
        findViewById(R.id.go).setOnClickListener(v -> search());
        search.setOnEditorActionListener((v, action, e) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH) search();
            return action == EditorInfo.IME_ACTION_SEARCH;
        });
        findViewById(R.id.cancel).setOnClickListener(v -> { setResult(RESULT_CANCELED, result); finish(); });
        findViewById(R.id.save).setOnClickListener(v -> save(result));
        show();
    }

    /** Other apps can open a setup screen too: only for a widget that is really there. */
    static boolean isOurs(Activity a, int id, Class<?> kind) {
        for (int x : WidgetKit.ids(a, kind)) if (x == id) return true;
        return false;
    }

    private void fillChannels() {
        channels.add("");
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(mesh.channels.values());
        names.addAll(mesh.weather.keySet());
        if (!w.channel.isEmpty()) names.add(w.channel);
        channels.addAll(names);
        List<String> shown = new ArrayList<>(channels);
        shown.set(0, getString(R.string.ws_any));
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, shown);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        channel.setAdapter(a);
        channel.setSelection(Math.max(0, channels.indexOf(w.channel)));
    }

    private void show() {
        findViewById(R.id.heard_part).setVisibility(heard.isChecked() ? View.VISIBLE : View.GONE);
        findViewById(R.id.internet_part).setVisibility(internet.isChecked() ? View.VISIBLE : View.GONE);
        place.setText(placed ? getString(R.string.ws_place, w.place) : getString(R.string.ws_no_place));
    }

    private void say(int text) {
        note.setText(text == 0 ? "" : getString(text));
        note.setVisibility(text == 0 ? View.GONE : View.VISIBLE);
    }

    private void take(double lat, double lon, String name) {
        if (!WeatherChoice.onEarth(lat, lon)) return;
        asked++;
        w.lat = WeatherChoice.round(lat);
        w.lon = WeatherChoice.round(lon);
        w.place = name;
        placed = true;
        found.removeAllViews();
        say(0);
        show();
    }

    // ---- this phone's place ----

    private void phone() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) locate();
        else requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, ASK);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] got) {
        if (code != ASK || got.length == 0) return;
        if (got[0] == PackageManager.PERMISSION_GRANTED) locate(); else say(R.string.ws_not_allowed);
    }

    private void locate() {
        Location l = Weather.lastKnown(this);
        boolean recent = l != null && System.currentTimeMillis() - l.getTime() < 3600000L;
        if (recent || Build.VERSION.SDK_INT < 30) { located(l); return; }
        say(R.string.ws_locating);
        int mine = ++asked;
        Weather.current(this, fresh -> { if (!isDestroyed() && mine == asked) located(fresh != null ? fresh : l); });
    }

    private void located(Location l) {
        // Where the phone was days ago is not where it is.
        if (l == null || System.currentTimeMillis() - l.getTime() > DAY) { say(R.string.ws_not_located); return; }
        take(l.getLatitude(), l.getLongitude(), getString(R.string.ws_here, WeatherChoice.round(l.getLatitude()), WeatherChoice.round(l.getLongitude())));
    }

    // ---- a place by its name ----

    private void search() {
        String text = search.getText().toString().trim();
        if (text.length() < 2) return;
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        found.removeAllViews();
        say(R.string.ws_searching);
        String url = Weather.searchUrl(text);
        int mine = ++asked;
        new Thread(() -> {
            JSONArray a = null;
            boolean failed = false;
            try { a = Weather.get(Weather.network(this), url).optJSONArray("results"); } catch (IOException | JSONException | RuntimeException e) { failed = true; }
            JSONArray results = a;
            int problem = failed ? R.string.ws_no_internet : a == null || a.length() == 0 ? R.string.ws_not_found : 0;
            runOnUiThread(() -> { if (!isDestroyed() && mine == asked) results(results, problem); });
        }, "places").start();
    }

    private void results(JSONArray a, int problem) {
        found.removeAllViews();
        say(problem);
        for (int i = 0; problem == 0 && i < Math.min(10, a.length()); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            double lat = o.optDouble("latitude"), lon = o.optDouble("longitude");
            String name = text(o, "name"), region = text(o, "admin1"), country = text(o, "country");
            if (name.isEmpty() || !WeatherChoice.onEarth(lat, lon)) continue;
            Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
            b.setAllCaps(false);
            b.setText(name + (region.isEmpty() ? "" : ", " + region) + (country.isEmpty() ? "" : ", " + country));
            b.setOnClickListener(v -> take(lat, lon, name));
            found.addView(b);
        }
    }

    private static String text(JSONObject o, String key) {
        String s = o.isNull(key) ? "" : Frame.clean(o.optString(key)).replace('\n', ' ');
        return s.length() > 60 ? s.substring(0, 60) : s;
    }

    private void save(Intent result) {
        if (internet.isChecked() && !placed) { missing(R.string.ws_need_place); return; }
        if (!internet.isChecked() && !heard.isChecked()) { missing(R.string.ws_need_one); return; }
        w.heard = heard.isChecked();
        w.internet = internet.isChecked();
        w.channel = channels.get(Math.max(0, channel.getSelectedItemPosition()));
        w.us = us.isChecked();
        Weather.choose(this, id, w);
        options.save();
        Radio.get(this).hold();
        if (!WeatherJob.due(this, WeatherJob.OLD).isEmpty()) WeatherJob.request(this, true);
        finish();
    }

    private void missing(int text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (options != null) options.keep(state);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isFinishing() && w != null) MeshStore.get(this).draw(new WeatherWidget());   // Android does not, after a setup screen
    }
}
