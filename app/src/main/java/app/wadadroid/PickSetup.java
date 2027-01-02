// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Which node a widget follows, or which chat it shows. */
public class PickSetup extends Activity {
    private static final String PICKED = "picked";
    private WidgetBase kind;
    private String picked;   // tapped, but not saved yet

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        Intent result = new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        boolean chat = WeatherSetup.isOurs(this, id, ChatWidget.class);
        if (!chat && !WeatherSetup.isOurs(this, id, NodeWidget.class)) { setResult(RESULT_CANCELED, result); finish(); return; }
        kind = chat ? new ChatWidget() : new NodeWidget();
        setResult(RESULT_OK, result);   // leaving with Back keeps the widget: a tap on it comes back here
        setContentView(R.layout.pick_setup);
        this.<TextView>findViewById(R.id.title).setText(chat ? R.string.ps_chat : R.string.ps_node);

        List<String> keys = new ArrayList<>(), names = new ArrayList<>();
        ListView list = findViewById(R.id.list);
        View save = findViewById(R.id.save);
        save.setEnabled(false);   // until there is something to choose from
        if (state != null) picked = state.getString(PICKED);
        list.setOnItemClickListener((l, v, at, x) -> picked = keys.get(at));
        MeshStore.get(this).work(() -> {   // also what was heard a moment ago
            MeshData d = MeshStore.get(this).latest();
            Map<String, String> all = chat ? chats(d) : nodes(d);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                keys.addAll(all.keySet());
                names.addAll(all.values());
                list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_single_choice, names));
                list.setEmptyView(findViewById(R.id.empty));
                save.setEnabled(true);
                int now = keys.indexOf(picked != null ? picked : chat ? ChatWidget.chat(this, id) : NodeWidget.node(this, id));
                if (now >= 0) { list.setItemChecked(now, true); list.setSelection(now); }
            });
        });
        CheckBox hide = findViewById(R.id.hide);
        hide.setVisibility(chat ? View.VISIBLE : View.GONE);
        hide.setChecked(MessagesWidget.hidesText(this, id));

        findViewById(R.id.cancel).setOnClickListener(v -> { setResult(RESULT_CANCELED, result); finish(); });
        save.setOnClickListener(v -> {
            int at = list.getCheckedItemPosition();
            if (at < 0 && !keys.isEmpty()) { Toast.makeText(this, chat ? R.string.ps_chat : R.string.ps_node, Toast.LENGTH_SHORT).show(); return; }
            SharedPreferences.Editor e = WidgetKit.prefs(this).edit();
            if (at >= 0 && chat) e.putString("chat " + id, keys.get(at));
            else if (at >= 0) e.putString("node " + id, keys.get(at)).putString("node name " + id, names.get(at));
            if (chat) e.putBoolean("hide " + id, hide.isChecked());
            e.apply();
            finish();
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (picked != null) state.putString(PICKED, picked);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isFinishing() && kind != null) MeshStore.get(this).draw(kind);   // Android does not, after a setup screen
    }

    /** Heard last first, then the rest by name. */
    private static Map<String, String> nodes(MeshData d) {
        Map<String, String> all = new LinkedHashMap<>();
        for (MeshData.Node n : d.byTime()) all.put(n.key, MeshData.nameOf(n));
        d.nodes.values().stream().filter(n -> n.heard == 0).sorted((a, b) -> MeshData.nameOf(a).compareToIgnoreCase(MeshData.nameOf(b)))
                .forEach(n -> all.put(n.key, MeshData.nameOf(n)));
        return all;
    }

    /** The ones with the newest messages first, then the channels, then the contacts. */
    private static Map<String, String> chats(MeshData d) {
        Map<String, String> all = new LinkedHashMap<>();
        for (int i = d.messages.size() - 1; i >= 0; i--) { String s = d.chatOf(d.messages.get(i)); all.putIfAbsent(s, d.chatName(s)); }
        for (String s : d.channels.values()) all.putIfAbsent("c:" + s, s);
        d.nodes.values().stream().filter(n -> n.contact && (n.type == MeshData.CHAT || n.type == MeshData.ROOM))
                .sorted((a, b) -> MeshData.nameOf(a).compareToIgnoreCase(MeshData.nameOf(b)))
                .forEach(n -> all.putIfAbsent("p:" + n.key.substring(0, 12), MeshData.nameOf(n)));
        return all;
    }
}
