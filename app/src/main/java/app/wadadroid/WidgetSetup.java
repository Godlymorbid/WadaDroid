// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

/** What a widget shows and how it looks, for every kind of widget. */
public class WidgetSetup extends Activity {
    private WidgetBase kind;
    private WidgetOptions options;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        Intent result = new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        for (WidgetBase w : WidgetKit.ALL) if (WeatherSetup.isOurs(this, id, w.getClass())) kind = w;
        if (kind == null) { setResult(RESULT_CANCELED, result); finish(); return; }
        setResult(RESULT_OK, result);   // leaving with Back keeps the widget as it is
        setContentView(R.layout.widget_setup);
        setTitle(kind.title());
        this.<TextView>findViewById(R.id.title).setText(kind.title());
        options = new WidgetOptions(this, findViewById(R.id.options), kind, id, state);
        findViewById(R.id.usual).setOnClickListener(v -> options.usual());
        findViewById(R.id.cancel).setOnClickListener(v -> { setResult(RESULT_CANCELED, result); finish(); });
        findViewById(R.id.save).setOnClickListener(v -> { options.save(); finish(); });
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (options != null) options.keep(state);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isFinishing() && kind != null) MeshStore.get(this).draw(kind);   // Android does not, after a setup screen
    }
}
